package dev.glintclient.feature;

public enum Category {
	HUD("HUD"),
	PVP("PvP"),
	QOL("QoL"),
	VISUAL("Visual"),
	/** Glint's own settings. Not shown as a card; reached from the menu's Settings entry. */
	GENERAL("Glint");

	public final String label;

	Category(String label) {
		this.label = label;
	}
}
