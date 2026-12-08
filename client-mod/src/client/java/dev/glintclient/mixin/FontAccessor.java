package dev.glintclient.mixin;

import net.minecraft.client.gui.Font;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Where the game's font gets its letters from, for Glint's smooth font to stand in front of. */
@Mixin(Font.class)
public interface FontAccessor {
	@Accessor("provider")
	Font.Provider glint$provider();
}
