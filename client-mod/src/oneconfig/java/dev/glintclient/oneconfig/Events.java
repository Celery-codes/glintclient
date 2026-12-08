package dev.glintclient.oneconfig;

import org.polyfrost.oneconfig.api.event.v1.events.Event;
import org.polyfrost.oneconfig.api.event.v1.invoke.EventHandler;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The handlers mods have registered, and telling them of events. */
public final class Events {
	private static final List<EventHandler<?>> handlers = new CopyOnWriteArrayList<>();

	private Events() {
	}

	public static void add(EventHandler<?> handler) {
		handlers.add(handler);
	}

	public static boolean remove(EventHandler<?> handler) {
		return handlers.remove(handler);
	}

	/** Tell every handler registered for this kind of event. One that fails doesn't stop the rest. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	public static void post(Event event) {
		for (EventHandler handler : handlers) {
			try {
				Class<?> wanted = handler.getEventClass();
				if (wanted != null && wanted.isInstance(event)) {
					handler.handle(event);
				}
			} catch (RuntimeException | LinkageError e) {
				Standin.LOG.warn("A handler for {} failed", event.getClass().getSimpleName(), e);
			}
		}
	}
}
