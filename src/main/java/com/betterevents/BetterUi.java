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

    /** Draws nothing without Better-UI, with a version that has no event HUD, or for a client that cannot show it. */
    static final Presentation.Hud EVENT_HUD = new Presentation.Hud() {
        @Override
        public boolean canShow(ServerPlayer player) {
            return ModList.get().isLoaded(MOD_ID) && HudApi.FOUND.map(api -> api.canShow(player)).orElse(false);
        }

        @Override
        public boolean show(ServerPlayer player, String json) {
            return ModList.get().isLoaded(MOD_ID) && HudApi.FOUND.map(api -> api.show(player, json)).orElse(false);
        }
    };

    private BetterUi() {
    }

    /** Opens the Events tab; false when Better-UI is missing here or the player's client cannot show it. */
    static boolean openEvents(ServerPlayer player) {
        return ModList.get().isLoaded(MOD_ID) && Api.FOUND.map(api -> api.openEvents(player)).orElse(false);
    }

    private record HudApi(Method canShow, Method show) {
        private static final Optional<HudApi> FOUND = find();
        private static boolean failureLogged;

        private static Optional<HudApi> find() {
            try {
                Class<?> network = Class.forName(PACKAGE + "Network");
                Method canShow = network.getMethod("canShowEvent", ServerPlayer.class);
                Method show = network.getMethod("showEvent", ServerPlayer.class, String.class);
                if (canShow.getReturnType() != boolean.class || show.getReturnType() != boolean.class) {
                    throw new NoSuchMethodException(canShow + " or " + show + " does not return a boolean");
                }
                return Optional.of(new HudApi(canShow, show));
            } catch (ReflectiveOperationException | LinkageError e) {
                LOGGER.info("This Better-UI version has no event HUD, events use the vanilla bar and titles: {}", e.toString());
                return Optional.empty();
            }
        }

        private boolean canShow(ServerPlayer player) {
            return call(canShow, player);
        }

        private boolean show(ServerPlayer player, String json) {
            return call(show, player, json);
        }

        private static boolean call(Method method, Object... arguments) {
            try {
                return (boolean) method.invoke(null, arguments);
            } catch (ReflectiveOperationException e) {
                // The event calls this every second.
                if (!failureLogged) {
                    failureLogged = true;
                    LOGGER.error("Better-UI failed to show an event, using the vanilla bar and titles", e);
                }
                return false;
            }
        }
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
