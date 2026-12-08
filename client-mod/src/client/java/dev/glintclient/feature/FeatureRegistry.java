package dev.glintclient.feature;

import dev.glintclient.hud.HudElement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every feature, in registration order, which is the order the menu shows them. */
public final class FeatureRegistry {
	private final List<Feature> features = new ArrayList<>();
	private final List<HudElement> hudElements = new ArrayList<>();

	public <F extends Feature> F register(F feature) {
		for (Feature existing : features) {
			if (existing.id.equals(feature.id)) {
				throw new IllegalArgumentException("Duplicate feature id: " + feature.id);
			}
		}
		features.add(feature);
		if (feature instanceof HudElement hud) {
			hudElements.add(hud);
		}
		return feature;
	}

	public List<Feature> all() {
		return Collections.unmodifiableList(features);
	}

	public List<HudElement> hudElements() {
		return Collections.unmodifiableList(hudElements);
	}
}
