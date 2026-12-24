package io.seragl.chaosraidrace.game;

import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.highlight.HighlightLog;
import io.seragl.chaosraidrace.team.GameTeam;
import io.seragl.chaosraidrace.team.TeamManager;
import io.seragl.chaosraidrace.ui.AnnouncementManager;
import io.seragl.chaosraidrace.ui.ScoreboardDisplay;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;

import it.unimi.dsi.fastutil.ints.IntList;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ゲーム終了後の結果発表（換算・順位・名場面・称号）を進行するクラス。
 */
public final class EndCeremony {

    /** セレモニー全体の長さ（tick） */
    private static final int LENGTH = 500;
    /** 順位発表を始める時刻（tick） */
    private static final int RANKING_START = 100;
    /** 順位を1つ発表する間隔（tick） */
    private static final int RANKING_STEP = 50;
    /** 発表する名場面の数 */
    private static final int HIGHLIGHT_COUNT = 8;

    private final TeamManager teamManager;
    private final AnnouncementManager announcements;
    private final ScoreboardDisplay scoreboard;
    private final HighlightLog highlights;
    private final Random random = new Random();

    /** 経過tick（-1=停止中） */
    private int tick = -1;
    private List<GameTeam> ranked = List.of();

    public EndCeremony(TeamManager teamManager, AnnouncementManager announcements,
                       ScoreboardDisplay scoreboard, HighlightLog highlights) {
        this.teamManager = teamManager;
        this.announcements = announcements;
        this.scoreboard = scoreboard;
        this.highlights = highlights;
    }

    /**
     * セレモニーを始める。
     */
    public void start(MinecraftServer server) {
        tick = 0;
        scoreboard.setGlitchMode(true);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, LENGTH, 255, false, false));
            player.addEffect(new MobEffectInstance(MobEffects.MINING_FATIGUE, LENGTH, 255, false, false));
            player.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, LENGTH, 255, false, false));
        }
        announcements.showGameEnd(server);
    }

    /**
     * 進行中かどうか。
     */
    public boolean isRunning() {
        return tick >= 0;
    }

    /**
     * 中断する。
     */
    public void cancel() {
        tick = -1;
    }

    /**
     * 毎ティック処理。
     *
     * @return このティックで終了した場合true
     */
    public boolean tick(MinecraftServer server) {
        if (tick < 0) return false;
        tick++;

        if (tick == 50) convertWallets(server);
        int winnerTick = RANKING_START + RANKING_STEP * (Math.max(1, ranked.size()) - 1);
        if (tick >= RANKING_START && tick <= winnerTick && (tick - RANKING_START) % RANKING_STEP == 0) {
            announceRank(server, ranked.size() - 1 - (tick - RANKING_START) / RANKING_STEP);
        }
        if (tick > winnerTick && tick <= winnerTick + 200 && tick % 20 == 0) launchFireworks(server);
        if (tick == winnerTick + 80) showHighlights(server);
        if (tick == winnerTick + 180) showTitles(server);

        if (tick < LENGTH) return false;
        tick = -1;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.removeEffect(MobEffects.SLOWNESS);
            player.removeEffect(MobEffects.MINING_FATIGUE);
            player.removeEffect(MobEffects.RESISTANCE);
        }
        return true;
    }

    /**
     * 残った消費Ptを累計Ptに換算し、順位を確定する。
     */
    private void convertWallets(MinecraftServer server) {
        StringBuilder sb = new StringBuilder("§6【換算】残った消費Ptの "
                + Math.round(CompetitiveConfig.walletConvertRate * 100) + "% を累計Ptに加算！");
        for (GameTeam team : teamManager.getAllTeams()) {
            int bonus = (int) ((team.getWalletScore() + team.getVaultScore()) * CompetitiveConfig.walletConvertRate);
            team.addTotalScore(bonus);
            sb.append("\n").append(team.getColor()).append(team.getDisplayName()).append("§f: ??? pt");
        }
        announcements.broadcast(server, sb.toString());
        ranked = teamManager.getTeamsRanked();
    }

    private void announceRank(MinecraftServer server, int index) {
        if (index < 0 || index >= ranked.size()) return;
        GameTeam team = ranked.get(index);
        // 同点は同順位として扱う
        int place = 1 + (int) ranked.stream().filter(t -> t.getTotalScore() > team.getTotalScore()).count();
        announcements.broadcast(server, "§6" + place + "位 " + line(team));
        if (index > 0) {
            announcements.playSound(server, SoundEvents.PLAYER_LEVELUP, 1.0f, 0.8f);
            return;
        }
        List<GameTeam> winners = ranked.stream()
                .filter(t -> t.getTotalScore() == team.getTotalScore()).toList();
        scoreboard.setGlitchMode(false);
        announcements.showWinner(server, String.join("・", winners.stream().map(GameTeam::getDisplayName).toList()));
        highlights.save(FabricLoader.getInstance().getGameDir().resolve("chaos-raid-race-results"),
                ranked.stream().map(t -> t.getDisplayName() + ": " + t.getTotalScore() + " pt").toList());
    }

    private static String line(GameTeam team) {
        return team.getColor() + team.getDisplayName() + "§f: "
                + NumberFormat.getInstance().format(team.getTotalScore()) + " pt";
    }

    private void showHighlights(MinecraftServer server) {
        List<String> lines = highlights.topHighlights(HIGHLIGHT_COUNT);
        if (!lines.isEmpty()) announcements.broadcast(server, block("今回の名場面", lines));
    }

    private void showTitles(MinecraftServer server) {
        List<String> lines = highlights.titles();
        if (!lines.isEmpty()) announcements.broadcast(server, block("称号", lines));
    }

    private static String block(String title, List<String> lines) {
        List<String> all = new ArrayList<>();
        all.add("§6§l=== " + title + " ===");
        lines.forEach(l -> all.add("§f" + l));
        return String.join("\n", all);
    }

    /**
     * 参加者の頭上に花火を打ち上げる。
     */
    private void launchFireworks(MinecraftServer server) {
        int[] colors = {0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0xFFFFFF};
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            FireworkExplosion explosion = new FireworkExplosion(FireworkExplosion.Shape.LARGE_BALL,
                    IntList.of(colors[random.nextInt(colors.length)]),
                    IntList.of(colors[random.nextInt(colors.length)]), true, true);
            ItemStack stack = new ItemStack(Items.FIREWORK_ROCKET);
            stack.set(DataComponents.FIREWORKS, new Fireworks(1, List.of(explosion)));
            ServerLevel level = player.level();
            level.addFreshEntity(new FireworkRocketEntity(level,
                    player.getX() + random.nextDouble() * 12 - 6, player.getY() + 6,
                    player.getZ() + random.nextDouble() * 12 - 6, stack));
        }
    }
}
