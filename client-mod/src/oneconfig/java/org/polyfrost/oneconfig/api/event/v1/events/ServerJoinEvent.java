package org.polyfrost.oneconfig.api.event.v1.events;

/** The player has joined a world or server. */
public final class ServerJoinEvent implements Event {
	public static final ServerJoinEvent INSTANCE = new ServerJoinEvent();

	public ServerJoinEvent() {
	}
}
