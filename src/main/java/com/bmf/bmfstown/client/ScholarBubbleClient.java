package com.bmf.bmfstown.client;

import com.bmf.bmfstown.entity.Resident;
import net.minecraft.resources.ResourceLocation;

/** Keeps the original scholar writing signal, rendered by the same icon slot as other jobs. */
public final class ScholarBubbleClient {
    private static final ResourceLocation BOOK = WorkerBubbleClient.icon("scholar");

    private ScholarBubbleClient() {}

    static ResourceLocation workIcon(Resident resident) {
        return resident.isScholarVisual() ? BOOK : null;
    }
}
