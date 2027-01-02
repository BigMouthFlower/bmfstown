package com.bmf.bmfstown.client;

import com.bmf.bmfstown.client.ui.TownIcons;
import com.bmf.bmfstown.entity.Resident;
import com.bmf.bmfstown.entity.profile.ProfessionType;
import net.minecraft.resources.ResourceLocation;

/** Keeps the original scholar writing signal, rendered by the same icon slot as other jobs. */
public final class ScholarBubbleClient {
    private static final ResourceLocation SCHOLAR = TownIcons.profession(ProfessionType.SCHOLAR);

    private ScholarBubbleClient() {}

    static ResourceLocation workIcon(Resident resident) {
        return resident.isScholarVisual() ? SCHOLAR : null;
    }
}
