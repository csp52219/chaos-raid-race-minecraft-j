package io.seragl.chaosraidrace.util;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

/**
 * プレイヤー操作の共通処理。
 */
public final class PlayerUtil {

    private PlayerUtil() {}

    /**
     * アイテムを渡す。持ちきれない分は足元に落とす。
     */
    public static void give(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack) || !stack.isEmpty()) {
            player.drop(stack, false);
        }
    }

    /**
     * スタック上限を超える本数にも対応して矢を渡す。
     */
    public static void giveArrows(ServerPlayer player, int count) {
        for (int left = count; left > 0; left -= 64) {
            give(player, new ItemStack(Items.ARROW, Math.min(64, left)));
        }
    }

    /**
     * 指定アイテムの所持数を返す。
     */
    public static int count(ServerPlayer player, Item item) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    /**
     * 埋まらない・落ちない位置を選んでテレポートする。ディメンション間の移動にも使える。
     */
    public static void teleportSafely(ServerPlayer player, ServerLevel level, BlockPos wanted) {
        Vec3 pos = SpawnLocator.safePlayerPos(level, wanted);
        player.teleport(new TeleportTransition(level, pos, Vec3.ZERO,
                player.getYRot(), player.getXRot(), TeleportTransition.DO_NOTHING));
        player.resetFallDistance();
    }

    /**
     * 競技に参加中（観戦・クリエイティブ以外）かどうか。
     */
    public static boolean isCompetitor(ServerPlayer player) {
        return !player.isSpectator() && !player.isCreative();
    }
}
