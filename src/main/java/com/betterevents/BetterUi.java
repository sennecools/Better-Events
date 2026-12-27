package com.betterevents;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.Optional;

/** Optional Better-UI integration. Server thread only. */
final class BetterUi {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String MOD_ID = "betterui";
    private static final String PACKAGE = "com.senne.betterui.";

    private BetterUi() {
    }

    /** Opens the Events tab; false when Better-UI is missing here or the player's client cannot show it. */
    static boolean openEvents(ServerPlayer player) {
        return ModList.get().isLoaded(MOD_ID) && Api.FOUND.map(api -> api.openEvents(player)).orElse(false);
    }

    private record Api(Method open, Object eventsTab) {
        // Set when this class is first used, so the lookup and its error happen at most once.
        private static final Optional<Api> FOUND = find();

        private static Optional<Api> find() {
            try {
                Class<?> tab = Class.forName(PACKAGE + "Tab");
                Method open = Class.forName(PACKAGE + "Network").getMethod("open", ServerPlayer.class, tab);
                if (open.getReturnType() != boolean.class) {
                    throw new NoSuchMethodException(open + " does not return a boolean");
                }
                return Optional.of(new Api(open, tab.getField("EVENTS").get(null)));
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.error("Incompatible Better-UI API, /event prints in chat instead of opening the Events tab", e);
                return Optional.empty();
            }
        }

        private boolean openEvents(ServerPlayer player) {
            try {
                return (boolean) open.invoke(null, player, eventsTab);
            } catch (ReflectiveOperationException e) {
                LOGGER.error("Better-UI failed to open the Events tab", e);
                return false;
            }
        }
    }
}
