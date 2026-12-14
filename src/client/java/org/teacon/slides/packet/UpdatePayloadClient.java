package org.teacon.slides.packet;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class UpdatePayloadClient {
    private UpdatePayloadClient() {
    }

    public static void send(UpdatePayload payload) {
        ClientPlayNetworking.send(payload);
    }
}
