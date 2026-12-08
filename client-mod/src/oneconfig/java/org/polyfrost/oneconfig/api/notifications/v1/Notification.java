package org.polyfrost.oneconfig.api.notifications.v1;

/** A message shown to the player for a moment. */
public final class Notification {
	public final String title;
	public final String message;

	Notification(String title, String message) {
		this.title = title;
		this.message = message;
	}
}
