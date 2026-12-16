package dev.glintclient.perf;

import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What one entry of the F3 screen wrote, in order: which of the screen's methods it
 * called, and with what. It passes everything on as it is written, and can write it all
 * again later.
 *
 * <p>An entry writes to {@link #recorder}, which has every interface the game's own
 * object has. Other mods add theirs to it and entries rely on them (Sodium's line under
 * the frame rate does), so one that had only the game's would crash the game.
 */
public final class DebugLines implements InvocationHandler {
	private record Call(Method method, Object[] arguments) {
	}

	public int tick = -1;
	private final List<Call> calls = new ArrayList<>();
	private DebugScreenDisplayer recorder;
	private DebugScreenDisplayer to;

	/** Starts over: what is written to the object this gives back goes on to {@code displayer} and is kept. */
	public DebugScreenDisplayer record(DebugScreenDisplayer displayer) {
		calls.clear();
		tick = -1;
		to = displayer;
		if (recorder == null) {
			// The displayer is a new object every frame, but always of the one class.
			recorder = (DebugScreenDisplayer) Proxy.newProxyInstance(
					displayer.getClass().getClassLoader(), displayer.getClass().getInterfaces(), this);
		}
		return recorder;
	}

	/** The entry is done writing. */
	public void done() {
		to = null;
	}

	/** Writes everything again. */
	public void again(DebugScreenDisplayer displayer) {
		for (int i = 0; i < calls.size(); i++) {
			Call call = calls.get(i);
			try {
				pass(displayer, call.method, call.arguments);
			} catch (RuntimeException | Error e) {
				throw e;
			} catch (Throwable e) {
				throw new IllegalStateException(e);
			}
		}
	}

	@Override
	public Object invoke(Object proxy, Method method, Object[] arguments) throws Throwable {
		if (method.getDeclaringClass() == Object.class) {
			return switch (method.getName()) {
				case "equals" -> proxy == arguments[0];
				case "hashCode" -> System.identityHashCode(proxy);
				default -> "Glint's copy of the debug screen's lines";
			};
		}
		if (to == null) {
			// Written to after the entry was done: there is no screen to put it on.
			return null;
		}
		if (arguments != null) {
			for (int i = 0; i < arguments.length; i++) {
				// The entry may go on to change its own list.
				if (arguments[i] instanceof Collection<?> lines) {
					arguments[i] = new ArrayList<>(lines);
				}
			}
		}
		calls.add(new Call(method, arguments));
		return pass(to, method, arguments);
	}

	private static Object pass(DebugScreenDisplayer displayer, Method method, Object[] arguments) throws Throwable {
		try {
			// The game's object is a class of no name that only its own package may use.
			method.setAccessible(true);
			return method.invoke(displayer, arguments);
		} catch (InvocationTargetException e) {
			throw e.getCause();
		}
	}
}
