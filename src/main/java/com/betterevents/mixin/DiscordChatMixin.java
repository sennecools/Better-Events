package com.betterevents.mixin;

import com.betterevents.BetterEvents;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.betterdiscordlink.minecraft.ChatDelivery", remap = false)
abstract class DiscordChatMixin {
    @Inject(method = "deliver(Ljava/lang/String;Lcom/google/gson/JsonObject;)V", at = @At("HEAD"), cancellable = true)
    private void betterevents$hideAnswer(String type, JsonObject data, CallbackInfo callback) {
        boolean hidden = switch (type) {
            case "chat.discord" -> betterevents$hides(data.get("text"))
                    || betterevents$hides(data.get("replyToText"))
                    || betterevents$hidesAttachment(data.get("attachmentLinks"))
                    || betterevents$hidesAttachment(data.get("attachments"));
            case "chat.edit" -> betterevents$hides(data.get("newContent"));
            case "chat.remote" -> betterevents$hides(data.get("text"));
            default -> false;
        };
        if (hidden) {
            callback.cancel();
        }
    }

    @Unique
    private static boolean betterevents$hidesAttachment(JsonElement attachments) {
        if (attachments instanceof JsonArray array) {
            for (JsonElement attachment : array) {
                if (betterevents$hides(attachment instanceof JsonObject link ? link.get("name") : attachment)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Better-Discord-Link drops formatting codes, so a code inside the answer would not be visible in game.
    @Unique
    private static boolean betterevents$hides(JsonElement value) {
        return value instanceof JsonPrimitive text && text.isString()
                && BetterEvents.hideChat(text.getAsString().replaceAll("(?s)§.?", ""));
    }
}
