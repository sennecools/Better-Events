package com.betterevents;

import java.util.Locale;
import java.util.Optional;

public enum EventType {
    SCAVENGER_HUNT(null, Mode.FINISH),
    FISHING_DERBY(null, Mode.RANKING),
    TRIVIA(null, Mode.ANSWER),
    WORD_SCRAMBLE(null, Mode.ANSWER),
    VARIETY_MOB_BOUNTY("atm10", Mode.FINISH),
    PRECISION_CRAFT("atm10", Mode.FINISH),
    TYPE_CATCH_CONTEST("allthemons", Mode.RANKING),
    BATTLE_BLITZ("allthemons", Mode.RANKING),
    APRICORN_HARVEST("allthemons", Mode.RANKING);

    enum Mode {
        RANKING, FINISH, ANSWER;

        String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final String requiredProfile;
    private final Mode mode;

    EventType(String requiredProfile, Mode mode) {
        this.requiredProfile = requiredProfile;
        this.mode = mode;
    }

    public boolean allowed(String profile) {
        return requiredProfile == null || requiredProfile.equalsIgnoreCase(profile);
    }

    Mode mode() {
        return mode;
    }

    public boolean flash() {
        return mode == Mode.ANSWER;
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
