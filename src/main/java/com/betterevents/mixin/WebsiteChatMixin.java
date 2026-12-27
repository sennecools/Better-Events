package com.betterevents.mixin;

import com.betterevents.BetterEvents;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.bettermap.mod.WebsiteChat$Message", remap = false)
abstract class WebsiteChatMixin {
    // A null message takes Better-Map's own rejection path, which answers the sender and keeps its pending count right.
    @Inject(
            method = "parse(Ljava/lang/String;Lcom/google/gson/JsonObject;)Lcom/bettermap/mod/WebsiteChat$Message;",
            at = @At("HEAD"), cancellable = true)
    private static void betterevents$rejectAnswer(String id, JsonObject request, CallbackInfoReturnable<Object> callback) {
        if (betterevents$hides(request.get("text"))
                || request.get("context") instanceof JsonObject context
                && context.get("reply") instanceof JsonObject reply
                && betterevents$hides(reply.get("text"))) {
            callback.setReturnValue(null);
        }
    }

    // The client drops formatting codes, so a code inside the answer would not be visible in game.
    @Unique
    private static boolean betterevents$hides(JsonElement value) {
        return value instanceof JsonPrimitive text && text.isString()
                && BetterEvents.hideChat(text.getAsString().replaceAll("(?s)§.?", ""));
    }
}
