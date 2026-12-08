package dev.glintclient.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * A binding's count of presses not yet acted on. The autoclicker adds to the attack or
 * use binding's own count: {@code KeyMapping.click} would add one to every binding on
 * that button, Glint's own keys included, so a key bound to Alt + Right Click would see
 * each automatic right click as another press of itself.
 */
@Mixin(KeyMapping.class)
public interface KeyMappingAccessor {
	@Accessor("clickCount")
	int glintclient$clickCount();

	@Accessor("clickCount")
	void glintclient$setClickCount(int count);
}
