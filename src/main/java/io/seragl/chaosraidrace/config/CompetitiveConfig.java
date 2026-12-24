package io.seragl.chaosraidrace.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.seragl.chaosraidrace.ChaosRaidRace;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * 競技性・物語性に関する設定。
 * {@code config/chaos-raid-race.json} の {@code competitive} セクションに、
 * フィールド名をそのままキーとして読み書きする。
 */
public final class CompetitiveConfig {

    // === 進行時刻（分） ===
    /** 中間スコア発表 */
    public static int midReportMinute = 60;
    /** 終盤フェーズ開始 */
    public static int latePhaseMinute = 80;
    /** 討伐Pt倍率アップ開始 */
    public static int lateMultiplierMinute = 100;

    // === 矢 ===
    /** 開始時に配る矢の本数 */
    public static int initialArrows = 64;
    /** エンド突入時に配る矢の本数 */
    public static int finalPhaseArrows = 64;
    /** エンドでのリスポーン時に保証する矢の本数 */
    public static int endRespawnMinArrows = 32;
    /** スケルトン系を倒したときに追加で落ちる矢（最小） */
    public static int skeletonArrowMin = 4;
    /** スケルトン系を倒したときに追加で落ちる矢（最大） */
    public static int skeletonArrowMax = 8;
    /** 矢の雨で1秒ごとに1人の周囲へ降る矢の本数 */
    public static int arrowRainPerSecond = 2;

    // === 中ボス ===
    /** ボスアリーナの中心X */
    public static int arenaCenterX = 0;
    /** ボスアリーナの中心Z */
    public static int arenaCenterZ = 0;
    /** ボスが離れられる距離（ブロック） */
    public static int bossLeashRadius = 40;
    /** 平地が見つからないときに中央の地形を整地するか */
    public static boolean bossClearTerrain = true;

    // === 視点固定 ===
    /** 視点固定の波の長さ（秒） */
    public static int viewLockWaveSeconds = 60;
    /** 視点固定の波の間隔（秒） */
    public static int viewLockRestSeconds = 60;

    // === ルール選択 ===
    /** 最下位チームによるルール選択を行うか */
    public static boolean ruleDraftEnabled = true;
    /** ルール選択を開始する時刻（分） */
    public static int ruleDraftStartMinute = 15;

    // === 賞金首・復讐 ===
    /** 賞金首になる連続キル数 */
    public static int bountyStreak = 3;
    /** 連続キル1回あたりの賞金 */
    public static int bountyPerKill = 50;
    /** 賞金の上限 */
    public static int bountyMax = 300;
    /** 首位チームのメンバーを倒したときの追加Pt（最終フェーズでは無効） */
    public static int leaderKillBonus = 40;
    /** 復讐成功時の追加Pt */
    public static int revengeBonus = 50;
    /** 同じ相手を倒しても報酬が出ない時間（秒） */
    public static int sameVictimCooldownSeconds = 120;

    // === ドッグタグ ===
    /** ドッグタグを有効にするか */
    public static boolean dogTagEnabled = true;
    /** 敵のタグを自拠点へ持ち帰ったときの累計Pt */
    public static int dogTagTotal = 80;
    /** 敵のタグを自拠点へ持ち帰ったときの消費Pt */
    public static int dogTagWallet = 80;
    /** 味方のタグを取り返したときの累計Pt */
    public static int dogTagRecoverTotal = 20;

    // === 金庫襲撃 ===
    /** 金庫襲撃を有効にするか */
    public static boolean vaultRaidEnabled = true;
    /** 襲撃解禁の開始時刻（分） */
    public static int[] vaultRaidMinutes = {70, 95};
    /** 襲撃解禁の長さ（分） */
    public static int vaultRaidDurationMinutes = 5;
    /** 奪取に必要な占拠時間（秒） */
    public static int vaultRaidHoldSeconds = 20;
    /** 占拠判定の半径 */
    public static int vaultRaidRadius = 5;
    /** 金庫から奪える割合 */
    public static double vaultRaidStealRate = 0.25;
    /** 襲撃成功時の累計Pt */
    public static int vaultRaidTotal = 100;

    // === 補給物資 ===
    /** 補給物資を有効にするか */
    public static boolean supplyDropEnabled = true;
    /** 最初の補給物資の時刻（分） */
    public static int supplyDropFirstMinute = 15;
    /** 補給物資の間隔（分） */
    public static int supplyDropIntervalMinutes = 10;
    /** 補給物資の投下半径 */
    public static int supplyDropRadius = 60;
    /** 最初に確保したチームの累計Pt */
    public static int supplyDropTotal = 50;

    // === 終了時 ===
    /** 終了時に消費Pt（財布＋金庫）を累計Ptへ換算する割合 */
    public static double walletConvertRate = 0.10;

    private CompetitiveConfig() {
        // インスタンス化禁止
    }

    /**
     * JSONから値を読み込む。存在しないキーや不正な値は現在の値を維持する。
     *
     * @param json {@code competitive} セクション
     */
    static void load(JsonObject json) {
        for (Field field : settings()) {
            if (!json.has(field.getName())) continue;
            try {
                JsonElement value = json.get(field.getName());
                Class<?> type = field.getType();
                if (type == int.class) field.setInt(null, value.getAsInt());
                else if (type == double.class) field.setDouble(null, value.getAsDouble());
                else if (type == boolean.class) field.setBoolean(null, value.getAsBoolean());
                else if (type == int[].class) field.set(null, toIntArray(value.getAsJsonArray()));
            } catch (ReflectiveOperationException | RuntimeException e) {
                ChaosRaidRace.LOGGER.warn("設定 competitive.{} が不正なため既定値を使います", field.getName());
            }
        }
    }

    /**
     * 現在の値をJSONに変換する。
     *
     * @return {@code competitive} セクション
     */
    static JsonObject toJson() {
        JsonObject json = new JsonObject();
        for (Field field : settings()) {
            try {
                Object value = field.get(null);
                switch (value) {
                    case Number n -> json.addProperty(field.getName(), n);
                    case Boolean b -> json.addProperty(field.getName(), b);
                    case int[] values -> {
                        JsonArray array = new JsonArray();
                        for (int v : values) array.add(v);
                        json.add(field.getName(), array);
                    }
                    default -> throw new IllegalStateException("未対応の型: " + field.getName());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        return json;
    }

    private static List<Field> settings() {
        List<Field> fields = new ArrayList<>();
        for (Field field : CompetitiveConfig.class.getDeclaredFields()) {
            int mod = field.getModifiers();
            if (Modifier.isPublic(mod) && Modifier.isStatic(mod) && !Modifier.isFinal(mod)) fields.add(field);
        }
        return fields;
    }

    private static int[] toIntArray(JsonArray array) {
        int[] values = new int[array.size()];
        for (int i = 0; i < values.length; i++) values[i] = array.get(i).getAsInt();
        return values;
    }
}
