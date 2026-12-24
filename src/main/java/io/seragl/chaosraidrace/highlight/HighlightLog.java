package io.seragl.chaosraidrace.highlight;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.game.GameTimer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 名場面と個人成績を記録し、終了時の名場面発表と称号に使うクラス。
 */
public final class HighlightLog {

    /** 個人成績の種類と、1位に与える称号 */
    public enum Stat {
        MOB_KILL("狩人", "Mob討伐"),
        PLAYER_KILL("処刑人", "プレイヤーキル"),
        TAG_BANKED("回収屋", "ドッグタグ回収"),
        BOSS_STEAL("横取り王", "ボス横取り"),
        REVENGE("復讐者", "復讐"),
        SUPPLY("一番乗り", "補給物資確保"),
        DEATH("不屈の魂", "デス");

        final String title;
        final String label;

        Stat(String title, String label) {
            this.title = title;
            this.label = label;
        }
    }

    private record Entry(int seconds, int weight, String text) {}

    private final GameTimer timer;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<Stat, Map<UUID, Integer>> stats = new EnumMap<>(Stat.class);
    private final Map<UUID, String> names = new HashMap<>();

    public HighlightLog(GameTimer timer) {
        this.timer = timer;
    }

    /**
     * 名場面を記録する。
     *
     * @param weight 重要度。大きいほど終了時の発表に選ばれやすい
     * @param text   内容
     */
    public void record(int weight, String text) {
        entries.add(new Entry(timer.getElapsedSeconds(), weight, text));
        ChaosRaidRace.LOGGER.info("[名場面] {} {}", timer.formatTime(), text);
    }

    /**
     * 個人成績を1加算する。
     */
    public void count(ServerPlayer player, Stat stat) {
        names.put(player.getUUID(), player.getName().getString());
        stats.computeIfAbsent(stat, s -> new HashMap<>()).merge(player.getUUID(), 1, Integer::sum);
    }

    /**
     * 個人成績を返す。
     */
    public int get(UUID uuid, Stat stat) {
        return stats.getOrDefault(stat, Map.of()).getOrDefault(uuid, 0);
    }

    /**
     * 重要度の高い名場面を、起きた順に並べて返す。
     */
    public List<String> topHighlights(int limit) {
        return entries.stream()
                .sorted(Comparator.comparingInt(Entry::weight).reversed())
                .limit(limit)
                .sorted(Comparator.comparingInt(Entry::seconds))
                .map(HighlightLog::format)
                .toList();
    }

    /**
     * 各成績の1位に与える称号の一覧を返す。
     */
    public List<String> titles() {
        List<String> lines = new ArrayList<>();
        for (Stat stat : Stat.values()) {
            stats.getOrDefault(stat, Map.of()).entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .ifPresent(e -> lines.add("【" + stat.title + "】" + names.get(e.getKey())
                            + "（" + stat.label + " " + e.getValue() + "回）"));
        }
        return lines;
    }

    /**
     * 切り抜き用に、全記録をテキストファイルへ保存する。
     *
     * @param dir     保存先
     * @param results 最終順位の行
     */
    public void save(Path dir, List<String> results) {
        List<String> lines = new ArrayList<>(results);
        lines.add("");
        lines.add("■ 称号");
        lines.addAll(titles());
        lines.add("");
        lines.add("■ 全記録（ゲーム内経過時間）");
        entries.stream().map(HighlightLog::format).forEach(lines::add);
        try {
            Files.createDirectories(dir);
            Path file = dir.resolve(LocalDateTime.now()
                    .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt");
            Files.write(file, lines);
            ChaosRaidRace.LOGGER.info("名場面の記録を保存しました: {}", file);
        } catch (IOException e) {
            ChaosRaidRace.LOGGER.error("名場面の記録を保存できませんでした: {}", e.getMessage());
        }
    }

    /**
     * 記録を消去する。
     */
    public void reset() {
        entries.clear();
        stats.clear();
        names.clear();
    }

    private static String format(Entry entry) {
        return String.format("%02d:%02d %s", entry.seconds / 60, entry.seconds % 60, entry.text);
    }
}
