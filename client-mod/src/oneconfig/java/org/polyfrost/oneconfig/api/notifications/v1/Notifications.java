package org.polyfrost.oneconfig.api.notifications.v1;

import dev.glintclient.oneconfig.Standin;

/** Short messages to the player. Shown by the stand-in's host; logged if there is none. */
public final class Notifications {
	private Notifications() {
	}

	public static Notification info(String title, String message, float duration) {
		Standin.notify(title, message);
		return new Notification(title, message);
	}

	public static Notification info(String title, String message) {
		return info(title, message, 0f);
	}

	/** What Kotlin callers that leave out the duration are compiled to call. */
	public static Notification info$default(String title, String message, float duration, int defaults, Object marker) {
		return info(title, message, duration);
	}
}
