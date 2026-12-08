package org.polyfrost.oneconfig.api.event.v1.invoke;

import dev.glintclient.oneconfig.Events;
import org.polyfrost.oneconfig.api.event.v1.events.Event;

/** Receives one kind of event once it is registered. */
public abstract class EventHandler<E extends Event> {
	/** @return true to stop the event where it can be stopped; ignored otherwise */
	public abstract boolean handle(E event);

	public abstract Class<E> getEventClass();

	public EventHandler<E> register() {
		Events.add(this);
		return this;
	}

	public boolean unregister() {
		return Events.remove(this);
	}
}
