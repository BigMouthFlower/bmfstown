package com.bmf.bmfstown.mixin;

import net.minecraft.client.model.AgeableListModel;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Ask the model which pieces are its head rather than guessing from its creature type. */
@Mixin(AgeableListModel.class)
public interface EerieHeadParts {
    @Invoker("headParts") Iterable<ModelPart> bmfstown$headParts();
}