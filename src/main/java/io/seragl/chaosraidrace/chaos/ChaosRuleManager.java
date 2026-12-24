package io.seragl.chaosraidrace.chaos;

import io.seragl.chaosraidrace.ChaosRaidRace;
import io.seragl.chaosraidrace.chaos.rules.*;
import io.seragl.chaosraidrace.base.BaseProtectionManager;
import io.seragl.chaosraidrace.config.CompetitiveConfig;
import io.seragl.chaosraidrace.config.GameConfig;
import io.seragl.chaosraidrace.game.GamePhase;
import io.seragl.chaosraidrace.game.GameTimer;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.util.*;
import java.util.function.Consumer;

/**
 * カオスルールの抽選・発動・終了を管理するマネージャー。
 */
public final class ChaosRuleManager {

    /** 禁止ペア（同時発動不可の組み合わせ） */
    private static final String[][] FORBIDDEN_PAIRS = {
            {"pacifist", "arrow_rain"}
    };

    /** ルール選択を始めるタイミング（切り替えの何tick前か） */
    private static final int DRAFT_LEAD_TICKS = 60 * 20;
    /** 予告を出すタイミング（切り替えの何tick前か） */
    private static final int PREVIEW_LEAD_TICKS = 30 * 20;

    /**
     * ルールの開始・終了を受け取るリスナー。
     */
    public interface Listener {
        /** ルールが発動した。 */
        void onActivated(MinecraftServer server, List<ChaosRule> rules);

        /** ルールが時間どおりに終わる。効果はまだ有効。 */
        void onNaturalEnd(MinecraftServer server, List<ChaosRule> rules);
    }

    private final GameTimer timer;
    private final RuleDraft draft;
    private final Listener listener;
    private final List<ChaosRule> allRules = new ArrayList<>();
    private final Deque<ChaosRule> rulePool = new ArrayDeque<>();
    private final List<ChaosRule> activeRules = new ArrayList<>();
    private final ChaosRule normalRule = new NormalRule();
    private final Random random = new Random();

    // ルール切り替え管理
    private int nextRuleChangeTick = 0;
    private boolean draftDone = false;
    private boolean prepared = false;
    private final List<ChaosRule> nextRules = new ArrayList<>();

    public ChaosRuleManager(GameTimer timer, RuleDraft draft, BaseProtectionManager baseProtection,
                            Consumer<ServerPlayer> onStillnessExplosion, Listener listener) {
        this.timer = timer;
        this.draft = draft;
        this.listener = listener;
        allRules.addAll(List.of(
                new StopAndDieRule(baseProtection, onStillnessExplosion),
                new ViewLockRule(), new PacifistRule(), new InventoryShuffleRule(),
                new ArrowRainRule(), new LowGravityRule(), new ChainBreakRule(),
                new RandomDropRule(), new GlowingRule(), new AlchemyRule(),
                new SprintXpRule(), new HappyMobRule()));
    }

    /**
     * ルールを開始する（ゲーム開始時に呼ぶ）。
     */
    public void start() {
        rulePool.clear();
        scheduleNext(GameConfig.PREP_MINUTES * 60 * 20);
    }

    /**
     * GMが時刻を動かした後に、次の切り替え時刻を合わせ直す。
     */
    public void resync() {
        int prepEnd = GameConfig.PREP_MINUTES * 60 * 20;
        scheduleNext(Math.max(prepEnd, timer.getElapsedTicks() + PREVIEW_LEAD_TICKS));
    }

    private void scheduleNext(int tick) {
        nextRuleChangeTick = tick;
        prepared = false;
        draftDone = false;
        nextRules.clear();
        draft.cancel();
    }

    /**
     * 毎ティック処理。
     */
    public void tick(MinecraftServer server) {
        GamePhase phase = timer.getCurrentPhase();
        if (phase == GamePhase.FINAL || phase == GamePhase.ENDED) return;

        for (ChaosRule rule : activeRules) {
            rule.tick(server);
        }

        int ticksUntilChange = nextRuleChangeTick - timer.getElapsedTicks();
        if (!activeRules.isEmpty() && ticksUntilChange == PREVIEW_LEAD_TICKS) {
            showWarning30s(server);
        }
        // 最終フェーズに入る切り替えでは新しいルールを出さない
        if (nextRuleChangeTick >= GameConfig.FINAL_PHASE_START_MINUTES * 60 * 20) return;

        if (!draftDone && !prepared && ticksUntilChange <= DRAFT_LEAD_TICKS) {
            draftDone = true;
            openDraft(server);
        }
        if (!prepared && ticksUntilChange <= PREVIEW_LEAD_TICKS) {
            prepareNextRules(server);
            showPreview(server);
        }
        if (ticksUntilChange > 0 && ticksUntilChange <= 200 && ticksUntilChange % 20 == 0) {
            showCountdown(server, ticksUntilChange / 20);
        }
        if (ticksUntilChange <= 0) {
            activateNextRules(server);
        }
    }

    /**
     * 最下位チームによるルール選択を始める。
     */
    private void openDraft(MinecraftServer server) {
        boolean started = timer.getElapsedMinutes() >= CompetitiveConfig.ruleDraftStartMinute;
        if (!CompetitiveConfig.ruleDraftEnabled || !started) return;
        List<ChaosRule> options = new ArrayList<>();
        refillPool(3);
        for (ChaosRule rule : rulePool) {
            if (options.size() < 3 && !activeRules.contains(rule)) options.add(rule);
        }
        draft.open(server, options);
    }

    /**
     * 次のルールを決める。
     */
    private void prepareNextRules(MinecraftServer server) {
        prepared = true;
        nextRules.clear();

        Optional<ChaosRule> chosen = draft.close(server);
        if (chosen.isPresent()) {
            rulePool.remove(chosen.get());
            nextRules.add(chosen.get());
        } else if (random.nextDouble() < GameConfig.NORMAL_RULE_WEIGHT && !activeRules.contains(normalRule)) {
            nextRules.add(normalRule); // Normalは常に単体発動
            return;
        } else {
            drawRule(null).ifPresent(nextRules::add);
        }

        // 発動する時刻が後半なら2枚同時
        boolean dual = nextRuleChangeTick >= GameConfig.DUAL_RULE_START_MINUTES * 60 * 20;
        if (dual && !nextRules.isEmpty()) {
            drawRule(nextRules.getFirst()).ifPresent(nextRules::add);
        }
    }

    /**
     * プールから1枚引く。発動中のルールと禁止ペアは避ける。
     *
     * @param partner 同時に発動するルール（1枚目を引く場合はnull）
     */
    private Optional<ChaosRule> drawRule(ChaosRule partner) {
        for (int attempt = 0; attempt < 2; attempt++) {
            for (ChaosRule rule : rulePool) {
                if (activeRules.contains(rule) || rule == partner) continue;
                if (partner != null && isForbiddenPair(partner.getId(), rule.getId())) continue;
                rulePool.remove(rule);
                return Optional.of(rule);
            }
            refillPool(allRules.size());
        }
        return Optional.empty();
    }

    /**
     * 残りが少なければ、プールに無いルールをシャッフルして末尾に足す。
     */
    private void refillPool(int required) {
        long usable = rulePool.stream().filter(r -> !activeRules.contains(r)).count();
        if (usable >= required) return;
        List<ChaosRule> missing = new ArrayList<>(allRules);
        missing.removeAll(rulePool);
        Collections.shuffle(missing, random);
        rulePool.addAll(missing);
    }

    /**
     * 禁止ペアかどうかチェックする。
     */
    private boolean isForbiddenPair(String id1, String id2) {
        for (String[] pair : FORBIDDEN_PAIRS) {
            if ((pair[0].equals(id1) && pair[1].equals(id2))
                    || (pair[0].equals(id2) && pair[1].equals(id1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 予告を表示する。
     */
    private void showPreview(MinecraftServer server) {
        StringBuilder ruleNames = new StringBuilder();
        for (int i = 0; i < nextRules.size(); i++) {
            if (i > 0) ruleNames.append(" + ");
            ruleNames.append(nextRules.get(i).getName());
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendSystemMessage(Component.literal(
                    "§e§l【予告】30秒後のルール → " + ruleNames));
            player.connection.send(new ClientboundSoundPacket(
                    SoundEvents.NOTE_BLOCK_HAT, SoundSource.MASTER,
                    player.getX(), player.getY(), player.getZ(),
                    0.5f, 0.5f, player.level().getRandom().nextLong()));
        }
        ChaosRaidRace.LOGGER.info("カオスルール予告: {}", ruleNames);
    }

    /**
     * カウントダウン表示。
     */
    private void showCountdown(MinecraftServer server, int seconds) {
        float pitch = 0.5f + (10 - seconds) * 0.15f;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendOverlayMessage(Component.literal("§c" + seconds));
            player.connection.send(new ClientboundSoundPacket(
                    SoundEvents.NOTE_BLOCK_HAT, SoundSource.MASTER,
                    player.getX(), player.getY(), player.getZ(),
                    1.0f, pitch, player.level().getRandom().nextLong()));
        }
    }

    /**
     * ルールを発動する。
     */
    private void activateNextRules(MinecraftServer server) {
        // 現在のルールを終了
        endCurrentRules(server, true);

        // 新ルールを発動
        activeRules.addAll(nextRules);
        for (ChaosRule rule : activeRules) {
            rule.activate(server);
        }

        // タイトル表示
        StringBuilder titleText = new StringBuilder();
        StringBuilder subtitleText = new StringBuilder();
        for (int i = 0; i < activeRules.size(); i++) {
            if (i > 0) {
                titleText.append(" + ");
                subtitleText.append(" / ");
            }
            titleText.append(activeRules.get(i).getTitleText());
            subtitleText.append(activeRules.get(i).getSubtitleText());
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(
                    Component.literal(titleText.toString())));
            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(
                    Component.literal(subtitleText.toString())));
            player.connection.send(new ClientboundSoundPacket(
                    Holder.direct(SoundEvents.LIGHTNING_BOLT_THUNDER), SoundSource.MASTER,
                    player.getX(), player.getY(), player.getZ(),
                    1.0f, 1.0f, player.level().getRandom().nextLong()));
        }

        // 次のルール変更をセット
        scheduleNext(timer.getElapsedTicks() + GameConfig.CHAOS_RULE_DURATION_MINUTES * 60 * 20);
        listener.onActivated(server, List.copyOf(activeRules));

        ChaosRaidRace.LOGGER.info("カオスルール発動: {}", activeRules.stream()
                .map(ChaosRule::getName).toList());
    }

    /**
     * 現在のルールを終了する。
     *
     * @param natural 時間どおりの終了ならtrue。GMによる中断・リセットならfalse
     */
    private void endCurrentRules(MinecraftServer server, boolean natural) {
        if (natural && !activeRules.isEmpty()) {
            listener.onNaturalEnd(server, List.copyOf(activeRules));
            activeRules.forEach(rule -> rule.onNaturalEnd(server));
        }
        for (ChaosRule rule : activeRules) {
            rule.deactivate(server);
        }
        if (!activeRules.isEmpty()) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                player.connection.send(new ClientboundSoundPacket(
                        Holder.direct(SoundEvents.PLAYER_LEVELUP), SoundSource.MASTER,
                        player.getX(), player.getY(), player.getZ(),
                        1.0f, 1.0f, player.level().getRandom().nextLong()));
            }
        }
        activeRules.clear();
    }

    /**
     * 残り30秒警告を表示する。
     */
    private void showWarning30s(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            player.sendOverlayMessage(Component.literal("§c残り30秒！"));
            player.connection.send(new ClientboundSoundPacket(
                    SoundEvents.NOTE_BLOCK_HAT, SoundSource.MASTER,
                    player.getX(), player.getY(), player.getZ(),
                    1.0f, 2.0f, player.level().getRandom().nextLong()));
        }
    }

    /**
     * ルールを強制発動する（GMコマンド用）。
     */
    public void forceActivateRule(MinecraftServer server, String ruleId) {
        endCurrentRules(server, false);
        getAllRules().stream()
                .filter(r -> r.getId().equals(ruleId))
                .findFirst()
                .ifPresent(rule -> {
                    activeRules.add(rule);
                    rule.activate(server);
                    listener.onActivated(server, List.of(rule));
                    ChaosRaidRace.LOGGER.info("ルールを強制発動: {}", rule.getName());
                });
    }

    /**
     * 現在のルールをスキップする（GMコマンド用）。
     */
    public void skipCurrentRule(MinecraftServer server) {
        endCurrentRules(server, false);
        resync(); // 30秒後に次のルール
        ChaosRaidRace.LOGGER.info("現在のルールをスキップしました");
    }

    /**
     * 現在アクティブなルールを取得する。
     */
    public List<ChaosRule> getActiveRules() {
        return Collections.unmodifiableList(activeRules);
    }

    /**
     * 全停止する。
     *
     * @param natural 最終フェーズ突入による終了ならtrue。リセットならfalse
     */
    public void stopAll(MinecraftServer server, boolean natural) {
        endCurrentRules(server, natural);
        nextRules.clear();
        draft.cancel();
    }

    /**
     * 次のルールに切り替わるまでの秒数を返す。
     */
    public int getSecondsUntilChange() {
        return Math.max(0, (nextRuleChangeTick - timer.getElapsedTicks()) / 20);
    }

    /**
     * 予告済みの次のルール名を返す。まだ決まっていなければ空文字。
     */
    public String getNextRuleNames() {
        return String.join(" + ", nextRules.stream().map(ChaosRule::getName).toList());
    }

    /**
     * 指定型のルールが発動中なら返す。
     */
    public <T extends ChaosRule> Optional<T> getActive(Class<T> type) {
        return activeRules.stream().filter(type::isInstance).map(type::cast).findFirst();
    }

    /**
     * ルール全一覧を返す。
     */
    public List<ChaosRule> getAllRules() {
        List<ChaosRule> rules = new ArrayList<>(allRules);
        rules.add(normalRule);
        return rules;
    }
}
