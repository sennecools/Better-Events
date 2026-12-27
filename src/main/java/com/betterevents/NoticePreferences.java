package com.betterevents;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The optional event notices, which players switch on and off in Better-UI. Server thread only. */
public final class NoticePreferences {
    static final String POPUP = "event.popup";
    static final String BAR = "event.bar";
    static final String CHAT = "event.chat";
    static final String PROGRESS = "event.progress";
    static final String FIREWORKS = "event.fireworks";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final List<String> KINDS = List.of(POPUP, BAR, CHAT, PROGRESS, FIREWORKS);

    static final NoticePreferences BETTER_UI = new NoticePreferences("com.senne.betterui.Notices");

    private record Api(MethodHandle wants, MethodHandle set) {
    }

    // Null when Better-UI is missing or older than its notice settings.
    private final Api api;
    private boolean failureLogged;

    NoticePreferences(String className) {
        api = find(className);
    }

    /** Every kind that this version obeys and whether the player gets it now; Better-UI finds this by reflection. */
    public static Map<String, Boolean> notices(ServerPlayer player) {
        return KINDS.stream().collect(Collectors.toUnmodifiableMap(kind -> kind,
                kind -> BETTER_UI.wants(player, kind, true)));
    }

    /** Whether Better-UI keeps the choices; without it nothing can be set. */
    boolean available() {
        return api != null;
    }

    boolean wants(ServerPlayer player, String kind, boolean fallback) {
        if (api == null) {
            return fallback;
        }
        try {
            return (boolean) api.wants().invokeExact(player, kind, fallback);
        } catch (Throwable failure) {
            if (!failureLogged) {
                failureLogged = true;
                LOGGER.warn("Better-UI could not tell which event notices a player wants", failure);
            }
            return fallback;
        }
    }

    /** Saves a choice; throws when that fails, so the command does not claim that it worked. */
    void set(ServerPlayer player, String kind, boolean on) {
        try {
            api.set().invokeExact(player, kind, on);
        } catch (Throwable failure) {
            throw new IllegalStateException("Better-UI could not save the choice for " + kind, failure);
        }
    }

    private static Api find(String className) {
        try {
            Class<?> notices = Class.forName(className);
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            return new Api(
                    lookup.findStatic(notices, "wants",
                            MethodType.methodType(boolean.class, ServerPlayer.class, String.class, boolean.class)),
                    lookup.findStatic(notices, "set",
                            MethodType.methodType(void.class, ServerPlayer.class, String.class, boolean.class)));
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | LinkageError incompatible) {
            LOGGER.warn("Better-UI has an unsupported notice API, its event switches do nothing", incompatible);
            return null;
        }
    }
}
