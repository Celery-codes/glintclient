package dev.glintclient.features;

/**
 * Added to the game's render state for living things ({@code LivingEntityRenderStateMixin}):
 * where in the overlay texture this entity's damage tint is, or -1 to leave the game's.
 */
public interface HurtTint {
	int glintclient$overlay();

	void glintclient$overlay(int packed);
}
