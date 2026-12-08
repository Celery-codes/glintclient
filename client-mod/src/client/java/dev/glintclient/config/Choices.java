package dev.glintclient.config;

/** Something chosen from a short list, which the menu shows as a dropdown. */
public interface Choices {
	/** What each option is called, in order. */
	String[] labels();

	/** Which option is chosen. */
	int index();

	void select(int index);

	/** Move to the next or previous option, wrapping around. */
	default void cycle(int direction) {
		select(Math.floorMod(index() + direction, labels().length));
	}
}
