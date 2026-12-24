package io.seragl.chaosraidrace.test;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.boss.BossArena;
import io.seragl.chaosraidrace.chaos.rules.ChainBreakRule;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.config.TimeTable;
import io.seragl.chaosraidrace.game.GameManager;
import io.seragl.chaosraidrace.game.GamePhase;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.pvp.DogTagManager;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.util.PlayerUtil;
import io.seragl.chaosraidrace.util.SpawnLocator;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 実サーバー上でゲーム進行を検証するテスト。
 * ゲームマネージャーは1つしかないため、全シナリオを1つのテストで順に実行する。
 */
public final class ChaosRaidRaceGameTest {

    private GameTestHelper helper;
    private MinecraftServer server;
    private ServerLevel level;
    private GameManager game;
    private ServerPlayer a;
    private ServerPlayer b;
    private ServerPlayer c;

    /**
     * 開始から結果発表までの一連のシナリオ。
     */
    @GameTest(maxTicks = 1200)
    public void fullScenario(GameTestHelper testHelper) {
        helper = testHelper;
        level = helper.getLevel().getServer().overworld();
        server = level.getServer();
        game = ChaosRaidRace.getGameManager();

        // テスト世界の地表に合わせて拠点の高さを決める
        GameConfig.TEAM_BASE_CENTERS = onSurface(GameConfig.TEAM_BASE_CENTERS);
        GameConfig.TEAM_BED_POSITIONS = onSurface(GameConfig.TEAM_BED_POSITIONS);

        a = join("Alice");
        b = join("Bob");
        c = join("Carol");
        game.getTeamManager().addPlayer(a.getUUID(), "teamA");
        game.getTeamManager().addPlayer(b.getUUID(), "teamB");

        startKeepsTeams();
        potionsHaveEffects();
        missionsAndFirstRule();
        chainBreakWorks();
        dogTagFlow();
        mobCountRecovers();
        supplyDropFlow();
        ruleDraftAndDualRules();
        vaultRaidFlow();
        lastHitAndSteal();
        // ここから先はエンティティの実時間の動きを見るため、サーバーのtickに任せる
        bossSurvivesInForest();
    }

    private void startKeepsTeams() {
        check(game.startGame(server), "開始できること");
        check(teamOf(a).getId().equals("teamA") && teamOf(b).getId().equals("teamB"), "開始後も編成が残ること");
        check(game.getTeamManager().getPlayerTeam(c.getUUID()).isPresent(), "未所属者が自動で振り分けられること");
        check(teamOf(c).getId().equals("teamC"), "人数の少ないチームに入ること");
        check(PlayerUtil.count(a, Items.ARROW) == CompetitiveConfig.initialArrows, "初期の矢の本数");
        check(game.getBaseProtection().isPlayerInOwnBase(a), "拠点に転送されること");
        check(!a.isInWall(), "転送先で埋まらないこと");
        check(!game.startGame(server), "二重に開始できないこと");
    }

    private void potionsHaveEffects() {
        teamOf(a).addWalletScore(5000);
        for (String id : List.of("arrow_slowness", "arrow_poison", "splash_harming", "lingering_poison")) {
            a.getInventory().clearContent();
            check(game.getShopManager().purchase(a, id), id + " を買えること");
            var contents = a.getInventory().getItem(0).get(DataComponents.POTION_CONTENTS);
            check(contents != null && contents.potion().isPresent(), id + " に効果があること");
        }
        teamOf(a).addWalletScore(-5000);
    }

    private void missionsAndFirstRule() {
        runTo(GameConfig.PREP_MINUTES * 60 + 1);
        check(!game.getChaosRuleManager().getActiveRules().isEmpty(), "準備フェーズ直後に最初のルールが発動すること");
        game.getChaosRuleManager().forceActivateRule(server, "happy_mob");
        runTicks(1); // 倍率は次のtickで反映される
        int before = teamOf(a).getTotalScore();
        for (int i = 0; i < 5; i++) kill(spawnAt(EntityType.CREEPER, a), a);
        runTicks(1);
        check(teamOf(a).getMissionFragments() == 1, "ミッション達成で欠片が増えること");
        check(teamOf(a).getTotalScore() == before + 400 + 5 * 3 * 2, "討伐2倍とミッション報酬: "
                + (teamOf(a).getTotalScore() - before));

        kill(spawnAt(EntityType.SKELETON, a), a);
        int dropped = level.getEntitiesOfClass(ItemEntity.class, a.getBoundingBox().inflate(8)).stream()
                .filter(e -> e.getItem().is(Items.ARROW)).mapToInt(e -> e.getItem().getCount()).sum();
        check(dropped >= CompetitiveConfig.skeletonArrowMin, "スケルトンが矢を落とすこと: " + dropped);
    }

    private void chainBreakWorks() {
        game.getChaosRuleManager().forceActivateRule(server, "chain_break");
        BlockPos origin = new BlockPos(60, 100, 60);
        for (int i = 0; i < 10; i++) level.setBlockAndUpdate(origin.east(i), Blocks.STONE.defaultBlockState());
        level.removeBlock(origin, false); // イベント発火時点では起点は空気になっている
        int broken = game.getChaosRuleManager().getActive(ChainBreakRule.class).orElseThrow()
                .performChainBreak(level, origin, Blocks.STONE, a, p -> true);
        check(broken == 9, "隣接する9個が連鎖で壊れること: " + broken);
    }

    private void dogTagFlow() {
        game.getChaosRuleManager().forceActivateRule(server, "normal");
        moveTo(a, new BlockPos(40, 0, 40));
        moveTo(b, new BlockPos(40, 0, 42));
        b.getInventory().add(new ItemStack(Items.IRON_SWORD));
        teamOf(b).addWalletScore(1000);
        int bWallet = teamOf(b).getWalletScore();

        kill(b, a);
        check(teamOf(b).getWalletScore() == bWallet - (int) (bWallet * GameConfig.DEATH_PENALTY_NORMAL),
                "通常デスの没収は1回だけ20%");
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, a.getBoundingBox().inflate(6));
        ItemEntity tag = drops.stream().filter(e -> DogTagManager.isTag(e.getItem())).findFirst().orElse(null);
        check(tag != null, "ドッグタグが落ちること");
        check(drops.stream().anyMatch(e -> e.getItem().is(Items.IRON_SWORD)
                && e.getItem().has(DataComponents.LORE)
                && !e.getItem().get(DataComponents.LORE).lines().isEmpty()), "遺品に銘が刻まれること");

        a.getInventory().add(tag.getItem().copy());
        tag.discard();
        int before = teamOf(a).getTotalScore();
        runTicks(20);
        check(teamOf(a).getTotalScore() == before, "拠点の外では得点にならないこと");
        moveTo(a, GameConfig.TEAM_BASE_CENTERS.get("teamA"));
        runTicks(20);
        check(teamOf(a).getTotalScore() == before + CompetitiveConfig.dogTagTotal, "拠点に持ち帰ると得点になること");

        // 復讐
        b = respawn(b);
        check(game.getBaseProtection().isPlayerInOwnBase(b), "ベッド未設定なら自拠点に復活すること");
        moveTo(b, new BlockPos(40, 0, 40));
        kill(a, b);
        a = respawn(a);
        check(game.getHighlights().get(b.getUUID(), HighlightLog.Stat.REVENGE) == 1, "復讐が記録されること");
    }

    private void mobCountRecovers() {
        moveTo(a, new BlockPos(60, 0, -60));
        // 上限(120)を超える数を湧かせては消し、累計ではなく生存数で管理されていることを確かめる
        int total = 0;
        for (int i = 0; i < 400 && total <= GameConfig.MAX_MOBS_TOTAL; i++) {
            game.getTimer().setElapsedTicks(12 * 60 * 20); // 他のイベントを起こさないよう時刻を止める
            game.getMobSpawnManager().tick(server);
            for (int t = 1; t < GameConfig.MOB_SPAWN_INTERVAL_SECONDS * 20; t++) game.getMobSpawnManager().tick(server);
            List<Mob> alive = game.getMobSpawnManager().getAliveMobs();
            check(alive.stream().noneMatch(Mob::isInWall), "Mobが壁に埋まって湧かないこと");
            total += alive.size();
            alive.forEach(Entity::discard);
        }
        check(total > GameConfig.MAX_MOBS_TOTAL, "累計が上限を超えても湧き続けること: " + total);
    }

    private void supplyDropFlow() {
        moveTo(a, new BlockPos(60, 0, -60));
        jumpTo(CompetitiveConfig.supplyDropFirstMinute * 60 - 70);
        runTicks(71 * 20);
        BlockPos chest = game.getSupplyDropManager().getChestPos().orElse(null);
        check(chest != null && level.getBlockState(chest).is(Blocks.CHEST), "補給物資が投下されること");
        int before = teamOf(a).getTotalScore();
        game.getSupplyDropManager().onTouched(server, a, chest);
        game.getSupplyDropManager().onTouched(server, b, chest);
        check(teamOf(a).getTotalScore() == before + CompetitiveConfig.supplyDropTotal, "最初の1人だけ得点になること");
    }

    private void ruleDraftAndDualRules() {
        // Cを最下位にして、切り替え45秒前（投票受付中）まで進める
        teamOf(a).addTotalScore(1000);
        teamOf(b).addTotalScore(1000);
        jumpTo(GameConfig.DUAL_RULE_START_MINUTES * 60 - 90);
        var rules = game.getChaosRuleManager();
        while (!game.getRuleDraft().isOpen() && rules.getActiveRules().size() < 2) runTicks(1);
        if (!game.getRuleDraft().isOpen()) runTo(game.getTimer().getElapsedSeconds()
                + GameConfig.CHAOS_RULE_DURATION_MINUTES * 60 - 45);
        check(game.getTeamManager().getLowestScoreTeam().orElseThrow() == teamOf(c), "Cが最下位であること");
        check(game.getRuleDraft().isOpen(), "投票が始まること");
        game.getRuleDraft().vote(a, 1);
        game.getRuleDraft().vote(c, 2);
        String chosen = game.getRuleDraft().close(server).orElseThrow().getName();
        check(!chosen.isEmpty(), "最下位チームの票でルールが決まること");
        jumpTo(GameConfig.DUAL_RULE_START_MINUTES * 60 + 60);
        int max = 0;
        for (int i = 0; i < 12; i++) {
            runTo(game.getTimer().getElapsedSeconds() + 60);
            max = Math.max(max, rules.getActiveRules().size());
        }
        check(max == 2, "後半はルールが2枚同時に発動すること: " + max);
    }

    private void vaultRaidFlow() {
        teamOf(b).addWalletScore(1000);
        teamOf(b).depositToVault(1000);
        int vault = teamOf(b).getVaultScore();
        jumpTo(CompetitiveConfig.vaultRaidMinutes[0] * 60 - 1);
        moveTo(b, new BlockPos(60, 0, -60));
        moveTo(a, GameConfig.TEAM_BASE_CENTERS.get("teamB"));
        runTicks(40);
        moveTo(b, GameConfig.TEAM_BASE_CENTERS.get("teamB"));
        runTicks(CompetitiveConfig.vaultRaidHoldSeconds * 20 + 40);
        check(teamOf(b).getVaultScore() == vault, "防衛側がいる間は奪われないこと");
        moveTo(b, new BlockPos(60, 0, -60));
        runTicks(CompetitiveConfig.vaultRaidHoldSeconds * 20 + 40);
        check(teamOf(b).getVaultScore() == vault - (int) (vault * CompetitiveConfig.vaultRaidStealRate),
                "占拠すると金庫の一部が奪われること: " + teamOf(b).getVaultScore());
        moveTo(a, new BlockPos(60, 0, 60));
    }

    private void lastHitAndSteal() {
        game.getChaosRuleManager().forceActivateRule(server, "normal");
        game.getBossManager().spawnBoss(server, 0);
        Mob boss = findBoss(EntityType.ZOMBIE);
        boss.invulnerableTime = 0;
        boss.hurtServer(level, level.damageSources().playerAttack(b), 200);
        int aBefore = teamOf(a).getTotalScore();
        int bBefore = teamOf(b).getTotalScore();
        kill(boss, a);
        check(teamOf(a).getTotalScore() == aBefore + 500, "ラストヒットのチームに報酬が入ること");
        check(teamOf(b).getTotalScore() == bBefore + 150, "最も削ったチームに貢献報酬が入ること");
        check(game.getHighlights().get(a.getUUID(), HighlightLog.Stat.BOSS_STEAL) == 1, "横取りが記録されること");
        check(!game.getBossManager().isBossActive(), "討伐後にボスがいなくなること");
    }

    /**
     * 中央を森で埋めてからウォーデンを出し、15秒後も無傷で残っていることを確かめる。
     */
    private void bossSurvivesInForest() {
        moveTo(a, new BlockPos(100, 0, -100));
        moveTo(b, new BlockPos(100, 0, -100));
        moveTo(c, new BlockPos(100, 0, -100));
        BossArena.setLoaded(level, true);
        for (int x = -30; x <= 30; x += 3) {
            for (int z = -30; z <= 30; z += 3) {
                int y = level.getMinY() + 4;
                for (int dy = 0; dy < 6; dy++) {
                    level.setBlockAndUpdate(new BlockPos(x, y + dy, z), Blocks.OAK_LOG.defaultBlockState());
                }
                level.setBlockAndUpdate(new BlockPos(x, y + 6, z), Blocks.OAK_LEAVES.defaultBlockState());
            }
        }
        game.getBossManager().spawnBoss(server, 2);
        Mob warden = findBoss(EntityType.WARDEN);
        check(!warden.isInWall(), "森の中でも埋まらずに出現すること");

        warden.invulnerableTime = 0;
        check(!warden.hurtServer(level, level.damageSources().inWall(), 50), "窒息ダメージを受けないこと");
        check(!warden.hurtServer(level, level.damageSources().fall(), 50), "落下ダメージを受けないこと");

        helper.runAfterDelay(300, () -> {
            check(!warden.isRemoved() && warden.isAlive(), "ウォーデンが地中へ帰らず残ること: " + warden.getRemovalReason());
            check(warden.getHealth() == warden.getMaxHealth(), "放置しても体力が減らないこと: " + warden.getHealth());
            // 石の中に埋められても脱出すること
            Vec3 at = warden.position();
            for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(at).offset(-2, 0, -2),
                    BlockPos.containing(at).offset(2, 9, 2))) {
                level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
            }
            helper.runAfterDelay(100, () -> {
                check(warden.isAlive() && !warden.isInWall(), "石に埋まっても救出されること");
                check(warden.getHealth() == warden.getMaxHealth(), "埋まっても体力が減らないこと");
                viewLockKeepsPosition();
            });
        });
    }

    private void viewLockKeepsPosition() {
        game.getChaosRuleManager().forceActivateRule(server, "view_lock");
        Vec3 before = a.position();
        runTicks(2);
        check(Math.abs(a.getXRot()) >= 79, "視点が固定されること");
        check(a.position().distanceTo(before) < 1, "視点固定で座標が動かないこと");
        finalPhaseAndCeremony();
    }

    private void finalPhaseAndCeremony() {
        // 結果発表まで通しで進める
        runTo(GameConfig.FINAL_PHASE_START_MINUTES * 60 + 1);
        check(game.getTimer().getCurrentPhase() == GamePhase.FINAL, "最終フェーズに入ること");
        check(game.getChaosRuleManager().getActiveRules().isEmpty(), "最終フェーズではルールがないこと");
        check(a.level().dimension() == Level.END && !a.isInWall(), "エンドの安全な場所に転送されること");
        check(game.canUseShop(a), "エンドの自陣でショップが使えること");

        a.setGameMode(GameType.SURVIVAL);
        a.removeAllEffects();
        teamOf(a).addWalletScore(1000);
        int wallet = teamOf(a).getWalletScore();
        kill(a, b);
        check(teamOf(a).getWalletScore() == wallet - (int) (wallet * GameConfig.DEATH_PENALTY_PVP_FINAL),
                "最終フェーズの没収は1回だけ30%");
        a = respawn(a);
        check(a.level().dimension() == Level.END, "エンドで復活すること");
        check(PlayerUtil.count(a, Items.ARROW) >= CompetitiveConfig.endRespawnMinArrows, "復活時に矢が補充されること");

        ServerLevel end = server.getLevel(Level.END);
        var crystal = EntityType.END_CRYSTAL.create(end, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        crystal.setPos(500, 200, 500);
        end.addFreshEntity(crystal);
        int before = teamOf(b).getTotalScore();
        crystal.hurtServer(end, end.damageSources().playerAttack(b), 1);
        check(teamOf(b).getTotalScore() == before + GameConfig.CRYSTAL_KILL_TOTAL, "クリスタルは壊した本人の得点になること");

        var dragon = EntityType.ENDER_DRAGON.create(end, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        dragon.setPos(500, 150, 500);
        end.addFreshEntity(dragon);
        before = teamOf(b).getTotalScore();
        dragon.hurt(end, dragon.head, end.damageSources().playerAttack(b), 100000);
        check(teamOf(b).getTotalScore() == before + GameConfig.ENDER_DRAGON_LAST_HIT_TOTAL,
                "エンドラ討伐の報酬が1回だけ入ること: " + (teamOf(b).getTotalScore() - before));

        runTo(GameConfig.TOTAL_MINUTES * 60 - 1);
        runTicks(1100);
        check(!game.getTimer().isRunning(), "結果発表が最後まで進んで終わること");
        check(!game.getScoreboardDisplay().isGlitchMode(), "スコアのバグ演出が解除されること");
        check(!game.getHighlights().titles().isEmpty(), "称号が決まること");
        game.resetGame(server);
        check(teamOf(a).getId().equals("teamA"), "リセット後も編成が残ること");
        shortPreset();
        helper.succeed();
    }

    /** 30分の短縮版が最後まで通ること。 */
    private void shortPreset() {
        TimeTable.SHORT.apply();
        check(game.startGame(server), "短縮版を開始できること");
        check(a.level() == level, "前回エンドにいてもオーバーワールドへ戻ること");
        runTo(TimeTable.SHORT.finalStart() * 60 + 1);
        check(game.getTimer().getCurrentPhase() == GamePhase.FINAL, "短縮版でも最終フェーズに入ること");
        runTo(TimeTable.SHORT.total() * 60 - 1);
        runTicks(1100);
        check(!game.getTimer().isRunning(), "短縮版が最後まで終わること");
        game.resetGame(server);
        TimeTable.configured().apply();
        check(GameConfig.TOTAL_MINUTES == 120, "本番用の時刻表に戻せること");
    }

    // ===== 補助 =====

    private Map<String, BlockPos> onSurface(Map<String, BlockPos> positions) {
        Map<String, BlockPos> adjusted = new HashMap<>();
        positions.forEach((id, pos) -> adjusted.put(id,
                pos.atY(SpawnLocator.surfaceY(level, pos.getX(), pos.getZ()).orElseThrow())));
        return adjusted;
    }

    private void check(boolean condition, String message) {
        helper.assertTrue(condition, message);
    }

    private GameTeam teamOf(ServerPlayer player) {
        return game.getTeamManager().getPlayerTeam(player.getUUID()).orElseThrow();
    }

    private void runTicks(int ticks) {
        for (int i = 0; i < ticks; i++) game.tick(server);
    }

    private void runTo(int seconds) {
        while (game.getTimer().getElapsedSeconds() < seconds) game.tick(server);
    }

    private void jumpTo(int seconds) {
        game.getTimer().setElapsedTicks(seconds * 20);
        game.onTimeJump();
        runTicks(1);
    }

    private Mob findBoss(EntityType<? extends Mob> type) {
        return level.getEntities(type, e -> game.getBossManager().isCurrentBoss(e)).stream()
                .findFirst().orElseThrow(() -> new IllegalStateException("ボスが見つかりません"));
    }

    private void moveTo(ServerPlayer player, BlockPos pos) {
        PlayerUtil.teleportSafely(player, level, pos);
    }

    private Mob spawnAt(EntityType<? extends Mob> type, ServerPlayer near) {
        Mob mob = type.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        mob.setPos(near.position().add(2, 0, 0));
        level.addFreshEntity(mob);
        return mob;
    }

    private void kill(net.minecraft.world.entity.LivingEntity target, ServerPlayer killer) {
        target.invulnerableTime = 0;
        if (target instanceof ServerPlayer player) {
            // 実クライアントが送る読み込み完了の通知を代わりに行う
            player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
            player.hasChangedDimension();
            player.removeAllEffects();
            player.setInvulnerable(false);
        }
        ServerLevel at = (ServerLevel) target.level();
        target.hurtServer(at, at.damageSources().playerAttack(killer), 100000);
        check(target.isDeadOrDying(), target.getName().getString() + " を倒せること");
    }

    private ServerPlayer respawn(ServerPlayer player) {
        // 実クライアントのリスポーンボタンと同じ経路を通す
        var connection = player.connection;
        connection.handleClientCommand(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
        runTicks(1);
        connection.player.setInvulnerable(true);
        return connection.player;
    }

    private ServerPlayer join(String name) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(
                new GameProfile(UUID.randomUUID(), name), false);
        ServerPlayer player = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(GameType.SURVIVAL);
        player.setInvulnerable(true); // ルールの爆発などで、意図しない場面で死なないようにする
        return player;
    }
}
