package io.seragl.chaosraidrace;

import io.seragl.chaosraidrace.command.CrrCommand;
import io.seragl.chaosraidrace.command.VaultCommand;
import io.seragl.chaosraidrace.config.ConfigLoader;
import io.seragl.chaosraidrace.config.TimeTable;
import io.seragl.chaosraidrace.event.BlockEvents;
import io.seragl.chaosraidrace.event.CombatEvents;
import io.seragl.chaosraidrace.event.PlayerEvents;
import io.seragl.chaosraidrace.game.GameManager;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * カオス・レイド・レース MOD のエントリーポイント。
 * サーバーサイド専用の Fabric MOD として動作する。
 */
public class ChaosRaidRace implements DedicatedServerModInitializer {

    public static final String MOD_ID = "chaos-raid-race";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final GameManager GAME_MANAGER = new GameManager();

    /**
     * ゲームマネージャーを返す（Mixinとテスト用）。
     */
    public static GameManager getGameManager() {
        return GAME_MANAGER;
    }

    @Override
    public void onInitializeServer() {
        LOGGER.info("カオス・レイド・レース MOD を初期化しています...");
        ConfigLoader.load(FabricLoader.getInstance().getConfigDir());
        TimeTable.rememberConfigured();

        ServerLifecycleEvents.SERVER_STARTED.register(server ->
                LOGGER.info("サーバー起動完了 - カオス・レイド・レース待機中"));
        ServerTickEvents.END_SERVER_TICK.register(GAME_MANAGER::tick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            CrrCommand.register(dispatcher, GAME_MANAGER);
            VaultCommand.registerVault(dispatcher, GAME_MANAGER);
            VaultCommand.registerShop(dispatcher, GAME_MANAGER);
            VaultCommand.registerRule(dispatcher, GAME_MANAGER);
        });

        new BlockEvents(GAME_MANAGER).register();
        new CombatEvents(GAME_MANAGER).register();
        new PlayerEvents(GAME_MANAGER).register();
        LOGGER.info("カオス・レイド・レース MOD の初期化が完了しました");
    }
}
