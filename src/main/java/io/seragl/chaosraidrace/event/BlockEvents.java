package io.seragl.chaosraidrace.event;

import io.seragl.chaosraidrace.chaos.ChaosRuleManager;
import io.seragl.chaosraidrace.chaos.rules.AlchemyRule;
import io.seragl.chaosraidrace.chaos.rules.ChainBreakRule;
import io.seragl.chaosraidrace.chaos.rules.RandomDropRule;
import io.seragl.chaosraidrace.game.GameManager;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Optional;
import java.util.Random;

/**
 * ブロックの破壊・使用に関するイベントを登録するクラス。
 */
public final class BlockEvents {

    /** ランダムドロップ用アイテムプール */
    private static final Item[] RANDOM_DROP_POOL = {
            Items.DIAMOND, Items.EMERALD, Items.GOLD_INGOT, Items.IRON_INGOT,
            Items.LAPIS_LAZULI, Items.REDSTONE, Items.COAL, Items.STICK,
            Items.ROTTEN_FLESH, Items.BONE, Items.STRING, Items.GUNPOWDER,
            Items.ENDER_PEARL, Items.SLIME_BALL, Items.GLOWSTONE_DUST
    };

    /** 錬金ドロップ用レアアイテムプール */
    private static final Item[] ALCHEMY_RARE_POOL = {Items.DIAMOND, Items.RAW_GOLD, Items.RAW_IRON};
    /** 錬金ドロップの確率 */
    private static final double ALCHEMY_CHANCE = 0.05;

    private final GameManager game;
    private final Random random = new Random();

    public BlockEvents(GameManager game) {
        this.game = game;
    }

    /**
     * イベントを登録する。
     */
    public void register() {
        // 拠点保護
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) ->
                game.getBaseProtection().canBreakBlock(pos, player));

        PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, blockEntity) -> {
            if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
                afterBreak(serverLevel, serverPlayer, pos, state);
            }
        });

        // 補給物資のチェストを開けた
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
                game.getSupplyDropManager().onTouched(serverLevel.getServer(), serverPlayer, hit.getBlockPos());
            }
            return InteractionResult.PASS;
        });
    }

    private void afterBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        game.getSupplyDropManager().onTouched(level.getServer(), player, pos);

        ChaosRuleManager rules = game.getChaosRuleManager();
        Block block = state.getBlock();
        boolean stone = block == Blocks.STONE || block == Blocks.DEEPSLATE || block == Blocks.COBBLESTONE;

        int broken = 1;
        Optional<ChainBreakRule> chain = rules.getActive(ChainBreakRule.class);
        if (chain.isPresent()) {
            broken += chain.get().performChainBreak(level, pos, block, player,
                    p -> !game.getBaseProtection().isInsideAnyBase(p));
            if (stone) game.getMissionManager().addProgress(player, "chain_break", broken);
        }

        if (rules.getActive(RandomDropRule.class).isPresent()) {
            player.drop(new ItemStack(RANDOM_DROP_POOL[random.nextInt(RANDOM_DROP_POOL.length)]), false);
        }

        // 連鎖で壊した石もすべて抽選する
        if (stone && rules.getActive(AlchemyRule.class).isPresent()) {
            for (int i = 0; i < broken; i++) {
                if (random.nextDouble() >= ALCHEMY_CHANCE) continue;
                player.drop(new ItemStack(ALCHEMY_RARE_POOL[random.nextInt(ALCHEMY_RARE_POOL.length)]), false);
                player.sendOverlayMessage(Component.literal("§e§l錬金成功！"));
                game.getMissionManager().addProgress(player, "alchemy", 1);
            }
        }
    }
}
