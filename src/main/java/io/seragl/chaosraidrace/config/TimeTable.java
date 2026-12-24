package io.seragl.chaosraidrace.config;

/**
 * ゲーム進行の時刻表。本番用とリハーサル用の短縮版を切り替えるために使う。
 * 単位はすべて分。
 */
public record TimeTable(int total, int prep, int finalStart, int dualRule, int ruleDuration, int[] bosses,
                        int midReport, int late, int lateMultiplier, int draftStart,
                        int supplyFirst, int supplyInterval, int[] raids, int raidDuration) {

    /** 30分のリハーサル用時刻表 */
    public static final TimeTable SHORT = new TimeTable(
            30, 2, 25, 10, 2, new int[]{5, 10, 18}, 15, 18, 22, 4, 4, 4, new int[]{12, 20}, 3);

    /** 設定ファイルを読み込んだ時点の時刻表 */
    private static TimeTable configured = capture();

    /**
     * 現在の設定値を本番用の時刻表として記録する。
     */
    public static void rememberConfigured() {
        configured = capture();
    }

    /**
     * 設定ファイルどおりの時刻表を返す。
     */
    public static TimeTable configured() {
        return configured;
    }

    /**
     * この時刻表をゲーム設定に反映する。
     */
    public void apply() {
        GameConfig.TOTAL_MINUTES = total;
        GameConfig.PREP_MINUTES = prep;
        GameConfig.FINAL_PHASE_START_MINUTES = finalStart;
        GameConfig.DUAL_RULE_START_MINUTES = dualRule;
        GameConfig.CHAOS_RULE_DURATION_MINUTES = ruleDuration;
        GameConfig.BOSS_SPAWN_MINUTES = bosses.clone();
        CompetitiveConfig.midReportMinute = midReport;
        CompetitiveConfig.latePhaseMinute = late;
        CompetitiveConfig.lateMultiplierMinute = lateMultiplier;
        CompetitiveConfig.ruleDraftStartMinute = draftStart;
        CompetitiveConfig.supplyDropFirstMinute = supplyFirst;
        CompetitiveConfig.supplyDropIntervalMinutes = supplyInterval;
        CompetitiveConfig.vaultRaidMinutes = raids.clone();
        CompetitiveConfig.vaultRaidDurationMinutes = raidDuration;
    }

    private static TimeTable capture() {
        return new TimeTable(GameConfig.TOTAL_MINUTES, GameConfig.PREP_MINUTES,
                GameConfig.FINAL_PHASE_START_MINUTES, GameConfig.DUAL_RULE_START_MINUTES,
                GameConfig.CHAOS_RULE_DURATION_MINUTES, GameConfig.BOSS_SPAWN_MINUTES.clone(),
                CompetitiveConfig.midReportMinute, CompetitiveConfig.latePhaseMinute,
                CompetitiveConfig.lateMultiplierMinute, CompetitiveConfig.ruleDraftStartMinute,
                CompetitiveConfig.supplyDropFirstMinute, CompetitiveConfig.supplyDropIntervalMinutes,
                CompetitiveConfig.vaultRaidMinutes.clone(), CompetitiveConfig.vaultRaidDurationMinutes);
    }
}
