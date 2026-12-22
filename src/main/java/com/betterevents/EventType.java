package com.betterevents;

import java.util.Locale;
import java.util.Optional;

public enum EventType {
    SCAVENGER_HUNT(null, false),
    FISHING_DERBY(null, false),
    TRIVIA(null, true),
    WORD_SCRAMBLE(null, true),
    VARIETY_MOB_BOUNTY("atm10", false),
    PRECISION_CRAFT("atm10", false),
    TYPE_CATCH_CONTEST("allthemons", false),
    BATTLE_BLITZ("allthemons", false),
    APRICORN_HARVEST("allthemons", false);

    private final String requiredProfile;
    private final boolean flash;

    EventType(String requiredProfile, boolean flash) {
        this.requiredProfile = requiredProfile;
        this.flash = flash;
    }

    public boolean allowed(String profile) {
        return requiredProfile == null || requiredProfile.equalsIgnoreCase(profile);
    }

    public boolean flash() {
        return flash;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<EventType> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String wanted = text.strip().toLowerCase(Locale.ROOT);
        for (EventType type : values()) {
            if (type.id().equals(wanted)) {
                return Optional.of(type);
            }
        }
        return Optional.empty();
    }
}
