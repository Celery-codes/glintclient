package dev.glintclient.profiles;

import java.util.Map;

/**
 * The keybinds of a settings profile saved in the Glint launcher.
 *
 * @param id    the profile's id, which is also its file's name
 * @param name  what the player called it, such as "PvP"
 * @param game  the game's keybinds and other mods', by the binding's name as the game
 *              saves it ({@code key.jump}) to the key ({@code key.keyboard.space})
 * @param glint Glint's own keybinds, by feature id and then setting id, to the binding,
 *              which may have modifiers ({@code alt+key.mouse.left})
 */
public record KeybindProfile(String id, String name, Map<String, String> game, Map<String, Map<String, String>> glint) {
}
